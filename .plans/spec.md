# Specification: Interactive Mobile Browser Toolbar & More Menu Quick Guide

## Overview
First-time mobile users opening a file browser in Ultimate File Manager Pro (Local storage, SD/USB removable storage, Network shares, or Online Cloud storage) encounter a compact top action bar and an expandable "More" menu containing key power-user tools like New Tab, Twin Window, Copy Folder Path, and Settings. This specification defines a one-time, replayable interactive spotlight walkthrough for Mobile that automatically appears the very first time a user opens any of these four browser sources, guides them across the top toolbar actions, and seamlessly transitions into the open "More" menu to highlight its core actions without navigating away from the screen.

## Platform & Flavour Scope
- **Platforms:** Mobile only (touch-based walkthrough; never displayed on Android TV).
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes:** Standalone File Browser (Local internal storage and SD/USB/SAF storage) and Standalone Network/Cloud Browser (Network shares and Online Cloud storage).

## User Stories
- As a first-time mobile user opening Local, SD/USB, Network, or Online Cloud storage, I want a brief, one-time visual walkthrough of the top bar and More menu so that I can quickly discover essential tools without hunting through icons.
- As a user who has already completed or skipped the quick guide on one storage type (e.g., Local), I do not want the guide to pop up again when I later open SD, Network, or Online Cloud storage.
- As a hands-on learner, I want to tap the highlighted More button to open the real More menu and step through New Tab, Twin Window, Copy Folder Path, and Settings without being unexpectedly navigated away from the guide.
- As a user in a hurry, I want to advance with a Next button, step backward with Back, or exit immediately with Skip at any point.
- As a returning user who forgot where a tool lives, I want to replay the quick guide on demand from the More menu whenever I need a refresher.

## Functional Requirements

### 1. Triggering, Persistence & Replay
- **FR-01 (Global One-Time Auto-Launch Across All Four Sources):** On Mobile, the quick guide must automatically launch the very first time the user opens any standalone browser for Local storage, SD/USB storage, Network storage, or Online Cloud storage.
- **FR-02 (Global "Seen" Persistence):** Once the user completes or skips the guide on whichever of the four sources they open first, the app must record that the quick guide has been seen globally and must not auto-launch it again on any of the four sources.
- **FR-03 (Settings Backup Compatibility):** The "browser quick guide seen" preference must be included in Settings Backup & Restore so the user's state transfers cleanly between devices.
- **FR-04 (On-Demand Replay):** Users must be able to replay the quick guide at any time via a dedicated entry in the browser's More options menu (available on Local, SD/USB, Network, and Online Cloud browsers). Replaying must start cleanly from Step 1 and must not alter the persisted "seen" state if dismissed early.
- **FR-05 (Non-Intrusive Launch Timing):** The guide must only auto-launch after the browser's normal header bar is laid out and visible, and must not collide with or obscure blocking startup dialogs (such as permission prompts, authentication/connection dialogs, or picker confirmation flows).
- **FR-06 (Skip in Picker / Chooser Modes):** The guide must never auto-launch when the browser is opened solely as a folder picker, file picker, or destination chooser.

### 2. Walkthrough Steps & Two-Phase Flow
- **FR-07 (Ordered Walkthrough Steps — Up to 12 Steps):** Across two seamless phases, the guide must walk the user through all visible controls in the following order (omitting any conditional or hidden item and adjusting the total step count automatically):
  - **Phase 1 — Top Action Bar:**
    1. **Search:** Spotlights the Search button and explains searching for files and folders in the current location.
    2. **View Mode:** Spotlights the View Mode button and explains switching between available file layouts (e.g., list and grid views).
    3. **Sort:** Spotlights the Sort button and explains sorting and filtering items.
    4. **New File / Folder:** Spotlights the New File / Folder button and explains creating new folders or files in the current directory.
    5. **Refresh / Index (Conditional):** Spotlights the Refresh / Index button and explains reloading or re-indexing the current location. **Only included when the Refresh / Index icon is currently visible in the top bar.**
    6. **More:** Spotlights the More (`⋮`) button and prompts the user to tap it to open additional browser tools.
  - **Phase 2 — Inside the Open "More" Menu:**
    7. **New Tab:** With the More menu open, spotlights **New Tab** and explains opening the current location in Tabbed Mode and managing multiple tabs.
    8. **Twin Window:** With the More menu open, spotlights **Twin Window** and explains launching dual-pane side-by-side browsing from the current location.
    9. **Flat View (Conditional):** With the More menu open, spotlights **Flat View** and explains viewing all indexed files across subfolders in a single flat list. **Only included on indexed drives when the Flat View menu item is visible.**
    10. **Copy Folder Path:** With the More menu open, spotlights **Copy Folder Path** and explains copying the current folder's path or address to the clipboard.
    11. **Safely Remove Drive (Conditional):** With the More menu open, spotlights **Safely Remove Drive** and explains safely unmounting/ejecting a removable drive before disconnecting it. **Only included on removable drives (e.g., SD/USB) when the Safely Remove Drive menu item is visible.**
    12. **Settings:** With the More menu open, spotlights **Settings** and explains accessing app configuration and customization.

### 3. Visual Presentation & Interaction Behavior
- **FR-08 (Spotlight Overlay & Directional Callout):** Each step must dim the surrounding screen with a clear spotlight cutout around the active target control, paired with an anchored callout card pointing to the target, displaying:
  - Step progress indicator (e.g., `Step X of Y`)
  - Step title and concise description
  - Interactive action hint / brief confirmation feedback
  - Navigation buttons: **Back** (hidden or disabled on Step 1), **Next** (labeled **Done** on the final step), and **Skip**.
- **FR-09 (Seamless Transition into the More Menu):** On the **More** step, either tapping the highlighted More button directly or tapping **Next** must open the real More menu and immediately advance to **New Tab**.
- **FR-10 (Non-Navigating & Non-Destructive Preview Inside the More Menu):** While on any More-menu step (**New Tab**, **Twin Window**, **Flat View**, **Copy Folder Path**, **Safely Remove Drive**, **Settings**), the More menu must remain open and visible. Tapping a highlighted menu item must NOT navigate away from the browser, open another screen, unmount/eject a removable drive, or dismiss the menu; instead, it must show brief confirmation feedback and advance to the next step (or complete the guide on the final step).
- **FR-11 (Safe Interaction on Top-Bar Steps):** On top-bar steps before **More**, users may advance either by tapping **Next** or by tapping the highlighted top-bar button. Tapping a highlighted top-bar button during the guide must provide brief confirmation feedback and advance without opening blocking sheets/dialogs or altering the user's current view state.
- **FR-12 (Backward Navigation & System Back Behavior):**
  - Tapping **Back** or pressing the system Back button on any step after Step 1 must return to the previous active step.
  - Stepping backward from the first More-menu step (**New Tab**) to the **More** button step must close the More menu cleanly before highlighting the More button again.
  - Pressing the system Back button on Step 1 must dismiss the guide without exiting the browser.
- **FR-13 (Clean Teardown):** Completing the guide on the final step or tapping **Skip** at any point (including while inside the More-menu phase) must cleanly close the More menu (if open), remove the spotlight and callout, and restore normal browser interaction.
- **FR-14 (Touch Containment):** While the guide is active, touches outside the active spotlight target and callout controls must be absorbed so they do not accidentally open files, scroll unexpectedly, or dismiss the More menu prematurely.

### 4. Dynamic Adaptation to Visible Controls
- **FR-15 (Auto-Skip Hidden or Conditional Controls):** If the Refresh / Index icon is hidden, if Flat View is not visible (non-indexed drive or not at root), if Safely Remove Drive is not visible (non-removable storage), if the user has hidden any top-bar icon via toolbar customization, or if a control is unavailable in the current context (e.g., New File / Folder hidden on a read-only location), the guide must automatically omit those steps and update the total step count (`Step X of Y`) so the user never sees a broken or misaligned spotlight.

## Non-Functional Requirements
- **NFR-01 (Visual Consistency):** Callouts, typography, buttons, and frosted-glass styling must adhere to UFM's mobile visual design standard (`UFMStandard`) and support all active app themes.
- **NFR-02 (Accessibility & Reduced Motion):** All interactive callout buttons must meet comfortable touch-target sizes (≥48dp), support TalkBack content descriptions, and respect system reduced-motion settings by disabling looping gesture animations when animations are turned off.
- **NFR-03 (Localization & RTL Support):** All guide titles, descriptions, hints, button labels, and replay menu labels must be externalized as translatable string resources with no hardcoded text, and spotlight/callout alignment must adapt cleanly in both LTR and RTL layouts.
- **NFR-04 (Smooth Rendering Performance):** Spotlight dimming, cutouts, and gesture pointer animations must render smoothly without frame drops or jank on mid-range mobile devices.
- **NFR-05 (Zero Proprietary Dependencies):** Must work identically across Google Play, Amazon, and FOSS (F-Droid) builds with no Google Play Services dependency.

## Edge Cases & Error States
- **Customized Toolbar Icons:** One or more top-bar buttons (such as Create New, Refresh, Sort, View Mode, or Search) are disabled in Toolbar Icons settings — those steps are skipped dynamically while the remaining steps (and the More menu steps) continue seamlessly.
- **Conditional More Menu Items:** On indexed drives (when Flat View is visible in the More menu), the guide includes **Flat View**; on removable drives (when Safely Remove Drive is visible in the More menu), the guide includes **Safely Remove Drive** and ensures tapping it during the guide never unmounts/ejects the drive. On storage types where either item is hidden, it is omitted cleanly with adjusted step counts.
- **Device Rotation / Window Resize:** Rotating the phone or resizing in split-screen/foldable mode while the guide is active (either on the top bar or inside the More menu) must recalculate spotlight and callout positions cleanly without crashing or leaving floating detached popups.
- **Activity Lifecycle Interruptions:** Backgrounding the app, receiving a call, or destroying the screen while the guide is active must dismiss overlays cleanly without leaking windows or falsely marking an unfinished replay/session as broken.
- **Network / Cloud Connection Failure:** If a Network share or Online Cloud folder fails to connect or displays an authentication/error dialog on entry, the guide must not appear over the error modal; it should only launch once the browser view is ready.
- **Selection Mode Active:** If the browser enters selection mode (replacing the normal top bar with the contextual selection header), the normal-header guide must not show misaligned cutouts over the selection header.
- **Replaying When More Menu Is Already Open:** Launching the replay from the More menu must first close the More menu and then cleanly begin Step 1 on the top bar.

## Out of Scope
- Android TV support (TV uses D-pad navigation and a separate header layout; touch walkthroughs are Mobile-only).
- Tabbed Browser — already covered by its own Tab Gestures Guide.
- Twin Window dual-pane mode — out of scope for this specification.
- File-selection contextual actions (Tools FAB / Quick Action Bar).
- Changes to the underlying behavior of Search, View Mode, Sort, Create New, Refresh / Index, New Tab, Twin Window, Flat View, Copy Folder Path, Safely Remove Drive, or Settings outside the guide.

## Success Criteria
- [ ] Opening Local, SD/USB, Network, or Online Cloud storage for the first time on Mobile automatically displays the interactive quick guide once the header is ready.
- [ ] Completing or skipping the guide on any one of the four sources prevents it from auto-launching on all four sources in future sessions, and that state survives Settings Backup & Restore.
- [ ] All visible steps (Search, View Mode, Sort, New File / Folder, Refresh / Index when visible, More → New Tab, Twin Window, Flat View on indexed drives, Copy Folder Path, Safely Remove Drive on removable drives, Settings) highlight their exact target controls with clear directional callouts and accurate step numbering.
- [ ] Advancing from the More step opens the real More menu and keeps it open through all active More-menu steps; tapping highlighted More-menu items advances the guide without navigating away from the browser or unmounting/ejecting a drive.
- [ ] Hidden or non-applicable conditional controls (Refresh / Index, Flat View, Safely Remove Drive, or customized-off toolbar icons) are automatically omitted with accurate adjusted step counts.
- [ ] System Back navigates backward step-by-step (closing the More menu when returning from New Tab to More) and dismisses on Step 1 without closing the browser.
- [ ] Users can replay the guide on demand from the More menu on Local, SD/USB, Network, and Online Cloud browsers without resetting their "seen" preference.
- [ ] The guide never appears on Android TV or when the browser is launched in a picker/chooser mode.
