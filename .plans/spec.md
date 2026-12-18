# Specification: Fix Android TV Playback Speed Picker Crash

## Overview
Fix a fatal crash (`IllegalStateException`) that occurs on Android TV when a user opens the playback speed picker from the media player's extra action controls. The playback speed picker must open reliably on Android TV, allow D-pad selection of playback speeds, and survive fragment state management without crashing.

## Platform & Flavour Scope
- **Platforms:** Android TV (crash site); Mobile (must remain unaffected)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Media Player)

## User Stories
- As an Android TV user watching or listening to media in the player, I want to open the playback speed picker from the player controls without the app crashing so that I can adjust playback speed with my remote.
- As an Android TV user, I want to clearly see which speed option is currently active and which option has D-pad focus so that I can navigate and select a speed comfortably.

## Functional Requirements
- FR-01: Opening the playback speed action from the media player controls on Android TV must display the playback speed picker panel without throwing an `IllegalStateException` or crashing.
- FR-02: The Android TV playback speed picker must display all supported playback speed presets (`0.25x`, `0.50x`, `0.75x`, `1.00x`, `1.25x`, `1.50x`, `1.75x`, `2.00x`, `2.50x`, `3.00x`, `4.00x`) and highlight the currently active speed.
- FR-03: Selecting a playback speed on Android TV must apply the chosen speed to the active playback session, display confirmation feedback, and dismiss the picker.
- FR-04: The playback speed picker must support Android state restoration / recreation cleanly when the system saves and restores fragment state.
- FR-05: Mobile playback speed selection behavior must remain unchanged.
- FR-06: **Android TV Focus & Button Readability Standard:**
  - **Focused State:** Every focusable item in the Android TV playback speed picker must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** The currently active playback speed option must visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette) so the user can always tell both which speed is active and where D-pad focus currently is.
  - **Unfocused State:** Every unfocused interactive control in the picker must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons—never static dark/black or low-contrast greyish text on a near-transparent dark background.

## Non-Functional Requirements
- NFR-01: Opening, navigating, and dismissing the playback speed picker on Android TV must be instantaneous with no noticeable UI lag.
- NFR-02: No other fragment-based dialogs in the player or app should exhibit the same non-recreatable fragment instantiation crash pattern.

## Edge Cases & Error States
- Pressing D-pad Back while the playback speed picker is open must dismiss the picker cleanly without changing the current playback speed.
- Selecting the already-active playback speed must apply cleanly and dismiss the picker without error.
- If the activity undergoes configuration change or instance state save/restore while the playback speed picker is open, the picker must recreate or dismiss cleanly without crashing.
- If playback ends or the player is closing when a speed is selected, no crash or leaked state should occur.

## Out of Scope
- Adding new playback speed presets or custom speed sliders on Android TV.
- Redesigning the Mobile playback speed bottom sheet.
- Modifying unrelated player extra actions or controls.

## Success Criteria
- [ ] Pressing the Playback Speed button in the media player on Android TV opens the speed picker without crashing.
- [ ] Selecting any speed preset on Android TV updates playback speed, shows confirmation feedback, and closes the picker.
- [ ] Pressing D-pad Back dismisses the picker cleanly without altering playback speed.
- [ ] Focused, Selected/Checked (unfocused), and Unfocused states in the Android TV speed picker meet the Android TV Focus & Button Readability Standard.
- [ ] Mobile playback speed picker continues to function as before.
- [ ] No remaining anonymous fragment subclasses exist in the codebase that could trigger the same `IllegalStateException`.
