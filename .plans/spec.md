# Specification: UI Theme Switcher (Default, Glassmorphism, Material Design)

**Source:** GitHub Issue [#99](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/99)

## Overview
Add a top-level UI theme switcher on mobile that allows users to seamlessly switch between three distinct visual styles: **Default**, **Glassmorphism**, and **Material Design**. The selected UI style is persisted, applied consistently across all mobile screens, dialogs, and browser modes, and integrated into Onboarding, Settings Backup & Restore, and Theme Pack export/import.

## Platform & Flavour Scope
- **Platforms:** Mobile only (phones and tablets). Android TV is out of scope and retains its existing TV interface.
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes:** All mobile browser containers — Standalone, Tabbed, and Twin Window (local, SAF, network, and cloud).

## User Stories
- As a mobile power user, I want to switch between Default, Glassmorphism, and Material Design UI styles so that the app matches my visual preference.
- As a new user going through Onboarding, I want to preview and pick my preferred UI style during initial setup so the app looks the way I want from first launch.
- As a user switching devices or sharing themes, I want my selected UI style to be included in Settings Backup & Restore and Theme Pack export/import so my visual setup transfers seamlessly.
- As an existing user who customized a color palette and theme mode, I want switching back to Default to restore my previously saved palette and mode without losing those preferences.

## Functional Requirements
- **FR-01 (Three UI Styles):** Provide a top-level UI style selector offering three mutually exclusive options:
  - **Default:** Preserves the current Ultimate File Manager visual design, color palettes, Light/Dark/AMOLED/System theme modes, Material You dynamic colors, and custom Theme Packs unchanged.
  - **Glassmorphism:** Applies an enhanced glassmorphic visual style featuring translucent frosted surfaces, backdrop blur where supported by the device/OS, luminous glass borders, and layered depth across cards, toolbars, navigation bars, bottom sheets, floating action bars, and dialogs.
  - **Material Design:** Applies a clean, opaque Material 3 visual style featuring solid tonal-elevated surfaces, crisp cards, toolbars, navigation bars, bottom sheets, floating action bars, and dialogs with no glass translucency or blur effects.
- **FR-02 (Top-Level Preset Override Behavior):**
  - When **Glassmorphism** or **Material Design** is selected, it acts as a top-level visual preset that overrides the active color palette and theme mode with that style's curated palette and surface treatment.
  - While Glassmorphism or Material Design is active, the Appearance screen clearly communicates that color palette and theme mode controls are overridden by the active UI style preset (so users are not confused about why palette/mode selections do not take effect).
  - The user's previously saved Default color palette and theme mode settings must remain preserved in storage and be automatically restored if the user switches back to **Default**.
- **FR-03 (Persistence & Default Value):**
  - Persist the selected UI style preference across app restarts and updates.
  - New installations and existing users upgrading from prior versions default to **Default** so there is no unexpected visual change on upgrade.
- **FR-04 (App-Wide Application on Mobile):**
  - Apply the active UI style consistently across all mobile screens, including the main storage dashboard, file and network browsers (Standalone, Tabbed, and Twin Window), toolbars, floating quick action bars, selection FABs, menus, bottom sheets, dialogs, dropdowns, option cards, media/preview tools, and Settings screens.
  - Switching UI style updates the active screen and all subsequent screens seamlessly without requiring a manual app force-close or restart.
- **FR-05 (Appearance Screen Integration):**
  - Present the UI style selector prominently at the top of the existing Appearance / Theme screen on mobile with clear visual previews or descriptive cards for **Default**, **Glassmorphism**, and **Material Design**, plus an unambiguous active-selection indicator.
  - Do not display the mobile UI style selector on Android TV.
- **FR-06 (Onboarding Integration):**
  - Include the UI style selector in the mobile Onboarding Appearance step so new users can choose between Default, Glassmorphism, and Material Design during setup and see the style applied immediately in the onboarding preview.
- **FR-07 (Settings Backup & Restore Integration):**
  - Include the UI style preference in Settings Backup export and Restore import so user selections transfer across devices.
  - Maintain full backward compatibility: importing an older backup without a UI style key leaves the setting at **Default** (or its existing value) without errors.
- **FR-08 (Theme Pack Export & Import Integration):**
  - Include the active UI style in Theme Pack exports and apply it when importing a Theme Pack on mobile.
  - Maintain full backward compatibility with existing Theme Packs that do not specify a UI style (defaulting to **Default**).
- **FR-09 (Localization):**
  - All new user-facing labels, descriptions, and status messages must be translatable string resources (no hardcoded English strings).

## Non-Functional Requirements
- **NFR-01 (Performance & Smooth Scrolling):** Glassmorphism blur and translucency effects must not cause noticeable frame drops or jank while scrolling large file lists, switching tabs, or using Twin Window mode.
- **NFR-02 (Graceful OS/Hardware Fallback):** On older Android versions or devices where hardware/OS backdrop blur is unsupported or disabled by system power-saving/accessibility settings, Glassmorphism must gracefully fall back to a high-legibility translucent frosted surface without visual artifacts or crashes.
- **NFR-03 (Readability & Contrast):** All three styles must maintain clear text, icon, and control legibility across all surfaces, dialogs, input fields, dropdowns, and selection states.
- **NFR-04 (Accessibility):** Respect system accessibility preferences (such as reduced transparency / high contrast where applicable) and maintain content descriptions for all style selector options.
- **NFR-05 (Clean Separation):** No Android TV regressions — TV layouts, D-pad focus rings, yellow focus highlights, selected states, and unfocused readability must remain completely unaffected.

## Edge Cases & Error States
- **Upgrading from an earlier app version:** Missing preference defaults cleanly to **Default**, preserving the user's exact existing appearance.
- **Corrupted or unknown stored style value (or imported from a future backup/Theme Pack):** Gracefully fall back to **Default** without crashing.
- **Switching styles mid-session with multiple open activities or tabs:** Back-stack activities, open tabs, and Twin Window panes reflect the newly chosen style when resumed or navigated to without mixed-style glitches.
- **Low-end devices or Android versions without native blur support:** Glassmorphism renders cleanly using frosted translucency and luminous borders without crashes, black backgrounds, or unreadable text.
- **Device configuration changes (rotation, split-screen, foldable resize, system dark-mode toggle):** Active UI style persists and renders consistently across configuration changes.
- **Importing a Theme Pack or Settings Backup on Android TV:** Any stored mobile UI style value is safely ignored on TV without affecting the TV theme.

## Out of Scope
- Android TV UI style switching (TV remains on its existing theme and D-pad focus design).
- Custom user-tunable blur radius, glass opacity sliders, or custom wallpaper pickers for Glassmorphism.
- Mixing Glassmorphism or Material Design presets with custom color palettes / Light-Dark-AMOLED overrides (since they are top-level presets).
- Adding new third-party icon packs or changing existing app icons.

## Success Criteria
- [ ] Mobile users can select **Default**, **Glassmorphism**, or **Material Design** from the Appearance screen and see the UI update immediately across all screens.
- [ ] **Default** preserves the current UFM appearance and all existing color palettes, theme modes, and Material You behavior unchanged.
- [ ] **Glassmorphism** renders frosted translucent surfaces, backdrop blur (with clean fallback where unsupported), luminous borders, and layered depth across screens, dialogs, and browser modes.
- [ ] **Material Design** renders clean, opaque Material 3 surfaces with tonal elevation and no glass or blur effects across screens, dialogs, and browser modes.
- [ ] Selecting Glassmorphism or Material Design overrides color palette/mode and clearly indicates this in the Appearance screen; switching back to Default restores the user's prior color palette and mode.
- [ ] The UI style selector is available and functional during mobile Onboarding.
- [ ] The selected UI style persists across app restarts and is preserved through Settings Backup & Restore and Theme Pack export/import (with backward compatibility for older files).
- [ ] Standalone, Tabbed, and Twin Window browser modes all reflect the active UI style on mobile across Google, Amazon, and FOSS flavours.
- [ ] Android TV appearance, layouts, and D-pad focus behavior remain completely unaffected.
- [ ] Scrolling performance and text/icon readability remain smooth and legible in all three styles.
