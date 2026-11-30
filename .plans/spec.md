# Specification: Interactive Mobile Tab Gestures Guide & Horizontal Tab Swiping

## Overview
Power-user tab gestures in Ultimate File Manager Pro's mobile Tabbed Browser (such as swiping down to duplicate, swiping up to close, double-tapping to rename, and long-pressing to reorder) are highly efficient but not immediately obvious to new users. In addition, users with multiple open tabs should be able to swipe left or right to switch smoothly between adjacent tabs. This specification defines both (1) horizontal swipe-to-switch navigation between open tabs and (2) a hybrid interactive walkthrough with spotlight highlights, directional pointers, and animated gesture cues that launches the first time a mobile user opens Tabbed Mode from any storage source (Local, SD/USB, Network, or Cloud) and can be replayed on demand.

## Platform & Flavour Scope
- **Platforms:** Mobile only (Tabbed Browser is not available on Android TV).
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes:** Tabbed Browser (applies across all tab storage types: Local, SD/USB/SAF, Network shares, and Online Cloud storage).

## User Stories
- As a mobile user with multiple tabs open, I want to swipe left or right across the browser pane to switch directly to the next or previous open tab so that navigating between folders and storage sources feels fast and fluid.
- As a mobile user opening Tabbed Mode for the first time (whether from Local, SD/USB, Network, or Cloud storage), I want an interactive guide with visual pointers to show me how tabs work so that I can immediately discover and use tab gestures.
- As a hands-on learner, I want to try each tab gesture directly on the highlighted tab or button and receive immediate confirmation when I perform it correctly.
- As a user who is in a hurry or already familiar with tabs, I want to advance through steps with a Next button or dismiss the entire guide at any time with a Skip button without being forced to perform every gesture.
- As a user practicing the "Swipe up to close" gesture, I want my original open tab to remain safe so that trying the guide never accidentally closes my workspace or kicks me out of Tabbed Mode.
- As an existing user who forgot a tab gesture, I want to replay the interactive guide on demand from the Tabbed Browser menu (and/or Settings) whenever I need a refresher.

## Functional Requirements

### 1. Triggering, Persistence & Replay
- **FR-01 (First-Time Auto-Launch Across All Tab Sources):** On Mobile, the interactive guide must automatically launch the first time the user opens Tabbed Mode, regardless of whether the initial tab is Local storage, SD/USB/SAF, a Network share, or Online Cloud storage.
- **FR-02 (Wait for Ready Tab Bar):** The guide must appear only after the tab strip is visible and laid out, and must not overlap or collide with any startup chooser dialog (e.g., if Tabbed Mode is launched directly into a New Tab picker, the guide waits until the picker is dismissed and the tab bar is active).
- **FR-03 (One-Time Auto-Show Persistence):** Once the user finishes or skips the guide, the app must record that the guide has been seen and must not auto-launch it on future Tabbed Mode sessions.
- **FR-04 (Settings Backup Compatibility):** The "tab guide seen" preference must be included in Settings Backup & Restore so user state persists across device transfers.
- **FR-05 (On-Demand Replay):** Users must be able to replay the interactive guide at any time from the Tabbed Browser options menu (e.g., "Tab Gestures Guide"), and optionally from Settings. Replaying the guide must start cleanly from Step 1 without altering the persisted "seen" state if dismissed early.

### 2. Horizontal Swipe-to-Switch Between Open Tabs
- **FR-06 (Swipe Left / Right to Switch Tabs):** When two or more tabs are open in Mobile Tabbed Mode, swiping left across the file browser content area must switch smoothly to the next open tab, and swiping right must switch smoothly to the previous open tab (respecting RTL direction where applicable).
- **FR-07 (Synchronized Tab Bar & Header State):** Switching tabs via horizontal swipe must keep the active tab highlight, tab strip scroll position (auto-scrolling the newly active tab into view), storage type badge, breadcrumbs, search state, and toolbar actions fully synchronized.
- **FR-08 (Boundary & Single-Tab Behavior):** When only one tab is open, or when swiping past the first or last tab, the view must not crash, wrap unexpectedly, or close the tab.
- **FR-09 (Gesture Coexistence):** Horizontal tab swiping must not interfere with vertical scrolling in file lists/grids, pull-to-refresh, or system/app edge gestures. If a tab is currently in inline-rename mode, swiping to another tab must commit the edit cleanly.

### 3. Interactive Walkthrough Flow & Covered Gestures
- **FR-10 (Core Gesture Coverage & Smart Step Order):** The guide must walk the user through all six core tab interactions in a safety-first order so that creating/duplicating a tab precedes switching, reordering, and closing:
  1. **Add a New Tab (`+` Button):** Highlights the `+` button in the tab strip and explains opening additional tabs from Local, SD/USB, Network, or Cloud storage.
  2. **Swipe Down to Duplicate:** Highlights the active tab and demonstrates swiping downward on the tab to duplicate it at its current location.
  3. **Swipe Left / Right to Switch Tabs:** Highlights the browser area / tab strip and demonstrates swiping left or right to switch smoothly between open tabs.
  4. **Long-Press & Drag to Reorder:** Highlights a tab and demonstrates holding and dragging horizontally to rearrange tabs.
  5. **Double-Tap to Rename:** Highlights a tab and demonstrates double-tapping to give the tab a custom name inline.
  6. **Swipe Up to Close:** Highlights a secondary/duplicate tab (when multiple tabs are open) or the active tab and demonstrates swiping upward to close a tab.
- **FR-11 (Hybrid Interactivity — Live Gesture or Manual Navigation):** On every step, the user must be able to proceed in either of two ways:
  - **Perform the gesture live** on the spotlighted target element, which executes the real tab action (subject to FR-13 safety), displays brief visual confirmation (e.g., checkmark / success cue), and automatically advances to the next step.
  - **Tap Next (or Done on the final step)** to advance without performing the gesture.
- **FR-12 (Navigation & Dismissal Controls):** Every step must display:
  - A step progress indicator (e.g., "Step 2 of 6" and/or progress dots).
  - A **Skip** control to exit the guide immediately from any step.
  - A **Back** control on steps after Step 1 to revisit a previous step.
  - A **Next** control (labeled **Done** / **Got It** on the final step).
- **FR-13 (Original Tab Protection):** Practicing "Swipe up to close" must never result in losing the user's original tab or exiting Tabbed Mode:
  - When multiple tabs are open (for example, after duplicating a tab in Step 2 or adding one in Step 1), the guide targets a non-original/duplicate tab so swiping up cleanly closes only that extra tab.
  - If only a single tab is open during the "Swipe up to close" step (e.g., because the user tapped Next on earlier steps), performing an upward swipe on that tab must be recognized as completing the step and advance/finish the guide **without** closing that sole tab or exiting Tabbed Mode.

### 4. Spotlight, Pointers & Visual Feedback
- **FR-14 (Spotlight Cutout & Target Isolation):** Each step must dim the rest of the screen while clearly illuminating the target UI element (the specific tab pill, `+` button, or horizontal swipe area) so the user's focus is directed immediately to where the gesture happens.
- **FR-15 (Touch Pass-Through & Accidental-Tap Guard):** Touch events inside the spotlighted target area must pass through naturally to the underlying tab, `+` button, or browser swipe area so real gestures work seamlessly. Touches on the dimmed backdrop outside the spotlight and callout card must be absorbed so users do not accidentally open files or trigger unrelated toolbar buttons while the guide is active.
- **FR-16 (Directional Pointer & Animated Gesture Cue):** Each step must display a callout card with a directional pointer aimed at the highlighted element and a clear, looping animated gesture indicator illustrating the required motion (tap, swipe down, swipe left/right, long-press & drag, double-tap, or swipe up).
- **FR-17 (Non-Obstructive Positioning):** The pointer callout card must position itself without covering the highlighted target or interfering with the required swipe path (vertical swipe on tabs or horizontal swipe across the browser area).

## Non-Functional Requirements
- **NFR-01 (UFMStandard & Theme Compliance):** The guide's callout card, buttons, and visual cues must adhere to `UFMStandard` styling (frosted glass aesthetic, clear visual hierarchy, high-contrast typography) and adapt cleanly to System, Light, Dark, AMOLED Black, and Material You themes.
- **NFR-02 (Localization & RTL Support):** All user-facing titles, descriptions, step counters, and button labels must be localizable with no hardcoded English strings, and directional pointers and animations must work cleanly in both LTR and RTL layouts.
- **NFR-03 (Accessibility):** All guide text, buttons, and step progress indicators must have appropriate content descriptions, readable contrast, and touch targets of at least 48dp for interactive buttons. Reduced-motion system preferences should be respected where applicable.
- **NFR-04 (Performance & Responsiveness):** Spotlight rendering and gesture animations must run smoothly without jank, layout thrashing, or blocking file loading in the active tab.
- **NFR-05 (Clean Lifecycle Management):** Dismissing or leaving Tabbed Mode while the guide is visible must cleanly tear down the overlay and animations with no leaked views, stuck touch intercepts, or crashes.
- **NFR-06 (Up-to-Date Dependencies & R8 Optimization):** Any new third-party library adopted to support the interactive spotlight/guide must use its latest stable release, be audited for bundled R8/ProGuard consumer rules, and preserve release R8 Optimization, Obfuscation, and Shrinking scores above 80%.

## Edge Cases & Error States
- **User skips Step 1 and Step 2 (only 1 tab open during Step 3 Switch, Step 4 Reorder & Step 6 Close):**
  - On Step 3 (Swipe Left/Right to Switch), if only 1 tab is open, swiping horizontally still explains the gesture clearly and allows tapping Next cleanly (without getting stuck waiting for a tab change that cannot occur).
  - On Step 4 (Reorder), long-pressing the single tab still gives helpful feedback or lets the user tap Next cleanly without crashing or getting stuck.
  - On Step 6 (Close), swiping up recognizes the gesture and finishes the guide without closing the user's only tab.
- **User taps `+` during Step 1 and cancels the New Tab picker:** The guide resumes cleanly on Step 1 (or advances if a tab was added) without losing spotlight alignment.
- **Inline Rename keyboard appears during Step 5 (Double-Tap to Rename):** When the user double-taps a tab and the soft keyboard opens for inline renaming, the guide must allow typing and committing the rename naturally, then confirm completion and advance once the rename finishes (or if the user cancels editing).
- **Horizontal tab swipe during multi-select mode or active search:** Swiping between tabs must cleanly handle active selection or search states without leaking selections across tabs or breaking the header state.
- **Tab strip scrolls horizontally or has many tabs open:** Before showing a step, the target tab or `+` button must be scrolled into view so the spotlight and pointer always align accurately with the target.
- **Screen rotation, split-screen, or window resize while guide is active:** The spotlight cutout and pointer callout must recalculate their anchor coordinates so they remain aligned with the target element.
- **System Back button / gesture pressed during guide:** Dismisses the guide cleanly (or steps back if appropriate) rather than immediately exiting Tabbed Mode to the Main Menu.
- **Active tab closes unexpectedly (e.g., removable USB/SD volume ejected during guide):** The guide must gracefully re-anchor to a remaining tab or dismiss cleanly without crashing.
- **Android TV devices:** The guide must never appear on Android TV (Tabbed Browser itself is Mobile-only).

## Out of Scope
- Android TV tab guides (Tabbed Browser is Mobile-only).
- Interactive walkthroughs for non-tab features (such as Twin Window, Main Menu tiles, file selection Tools FAB, or Standalone File/Network Browsers).
- Covering toolbar actions outside the tab strip (e.g., Search, Sort, View Mode, Twin Window shortcut) or clipboard cut/copy badges in this initial guide.
- Adding new tab gestures beyond the six covered interactions (Add, Duplicate, Swipe Left/Right to Switch, Reorder, Double-Tap to Rename, Swipe Up to Close).

## Success Criteria
- [ ] When two or more tabs are open on Mobile, swiping left or right across the browser pane smoothly switches to the adjacent open tab and keeps the tab bar highlight, scroll position, storage badge, and breadcrumbs synchronized.
- [ ] Opening Tabbed Mode for the first time on Mobile from Local, SD/USB, Network, or Cloud storage automatically launches the interactive guide once the tab strip is ready.
- [ ] All six core interactions (Add tab `+`, Swipe down to duplicate, Swipe left/right to switch tabs, Long-press & drag to reorder, Double-tap to rename, Swipe up to close) are presented in safety-first order with accurate spotlight cutouts, directional pointers, and animated gesture cues.
- [ ] On every step, the user can either perform the gesture live (with immediate confirmation and automatic advancement) or use Next / Back / Skip controls.
- [ ] Performing "Swipe up to close" during the guide never leaves the user with zero tabs or unexpectedly exits Tabbed Mode, whether they have multiple tabs open or only one.
- [ ] After completing or skipping the guide, reopening Tabbed Mode does not auto-launch the guide again, and this preference is preserved by Settings Backup & Restore.
- [ ] Selecting the replay option in the Tabbed Browser menu relaunches the guide from Step 1 cleanly.
- [ ] The guide handles keyboard appearance (during rename), tab strip scrolling, screen rotation, and system Back presses without misalignment, stuck overlays, or crashes.
- [ ] All UI elements follow `UFMStandard`, support Light/Dark/AMOLED/Material You themes, contain no hardcoded English strings, and maintain >80% R8 optimization scores.
