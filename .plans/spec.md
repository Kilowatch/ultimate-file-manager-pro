# Specification: Onboarding Wizard — UFM Media Player Engine Step

## Overview
Add a new dedicated step to the Quick Setup (onboarding) wizard on both Mobile and Android TV that lets users choose their default UFM Media Player engine: **Standard Player** or **MPV Player**. **Standard Player** is selected by default, accompanied by clear guidance recommending Standard when unsure, a prominent warning when **MPV Player** is selected that unsupported devices may experience video lag and playback issues, and instructions explaining where the setting can be changed later.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to the Quick Setup / onboarding wizard)

## User Stories
- As a new Mobile or Android TV user, I want to choose between the Standard Player and the MPV Player during initial setup so that video playback works best on my device from the start.
- As an unsure user, I want clear guidance telling me to keep **Standard Player** if I am unsure so that I avoid accidental playback problems.
- As a user considering **MPV Player**, I want a clear warning explaining that if MPV is unsupported on my device, videos will lag and have playback issues so that I can make an informed choice.
- As any user, I want to know where I can change the media player engine later (in Settings under **Media & Player Settings**) so that I am not locked into my onboarding choice.
- As a returning user re-running the Quick Setup Wizard from Settings, I want this step included consistently so that I can review or update my preferred player engine.

## Functional Requirements
- FR-01: Add a **UFM Media Player** selection step to the Quick Setup (onboarding) wizard on both **Mobile** and **Android TV**, updating the wizard step count indicator accurately for both platforms (e.g., 13 total steps on Mobile, 10 total steps on Android TV, with conditional App Lock handling preserved).
- FR-02: Present two selectable option cards matching the onboarding wizard's visual style:
  - **Standard Player** (default selection, with a concise description noting smooth, reliable hardware-backed playback on most devices).
  - **MPV Player** (with a concise description noting expanded format, codec, and advanced subtitle support for capable devices).
- FR-03: Display **Standard Player** selected by default for first-time setup. When a user re-runs the wizard in reconfigure mode, pre-select their currently saved engine preference (falling back to Standard if not previously set or if another mode was stored).
- FR-04: Display clear inline guidance stating that **if the user is unsure, they should use Standard Player**.
- FR-05: When **MPV Player** is selected, clearly display a prominent warning message stating that **if MPV is unsupported on the device, videos will lag and have playback issues**.
- FR-06: Clearly state in the step content where the player engine setting can be changed later: **Settings → Media & Player Settings**.
- FR-07: Persist the user's selected player engine when advancing via **Next** (or finishing via **Start Browsing** if this is the final step) and when using **Skip Remaining**.
- FR-08: Ensure progressive skip behavior applies the **Standard Player** default if the user skips from an earlier step before reaching the UFM Media Player step (unless in reconfigure mode where existing user choices are preserved unless overwritten—follow the existing wizard's reconfigure/skip convention).
- FR-09: Support **Back** and **Next** navigation cleanly across neighboring wizard steps on both Mobile and Android TV with no broken step numbering or skipped/duplicated steps.
- FR-10: Use localized string resources for all titles, option labels, descriptions, guidance notes, warning text, and settings-location notes (no hardcoded English text), and keep translations synchronized via the project's verification workflow.
- FR-11: **Android TV Focus & Readability Compliance:**
  - **Focused State:** Every focusable control on the TV step (Back button, Standard Player card, MPV Player card, Skip button, Next / Start Browsing button) MUST display the standard yellow focus highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text/icons on buttons and a prominent focus outline/marker on option cards.
  - **Selected / Checked State (Unfocused):** The active player engine option card (**Standard Player** or **MPV Player**) MUST visibly indicate its selected state even when unfocused (accent-tinted surface / 2dp accent border / visible Selected badge with crisp white text, respecting the active Colorblind Palette) so the user can always distinguish the current selection from the current D-pad focus position.
  - **Unfocused State (Buttons & Controls):** Every unfocused TV button and option card MUST remain clearly readable with visible frosted-glass surfaces/borders and crisp bright primary (white) text/icons — never low-contrast dark/grey text on dark glass. The MPV warning callout and the "where to change later" guidance note must remain clearly legible at all times on TV from a viewing distance.

## Non-Functional Requirements
- NFR-01: **Visual & UX Consistency:** Match the layout, frosted-glass styling, typography, spacing, header, footer, and slide transitions of existing onboarding wizard steps on both Mobile and Android TV.
- NFR-02: **Accessibility:** Provide meaningful content descriptions and logical focus/reading order for TalkBack and D-pad navigation; ensure the MPV warning is announced or reachable clearly when selected.
- NFR-03: **Zero Startup Impact:** Do not block the UI thread or trigger heavy video engine initialization while rendering the onboarding step.
- NFR-04: **Settings Consistency:** The chosen engine must immediately reflect inside **Settings → Media & Player Settings** and take effect the next time a video is opened in the UFM Media Player.

## Edge Cases & Error States
- **App Lock Unavailable (No Secure Screen Lock):** Skipping the conditional App Lock step must still display accurate step transitions and step numbering without leaving gaps or skipping the UFM Media Player step.
- **Reconfigure Mode:** Opening the Quick Setup Wizard from Settings must include the UFM Media Player step, respect the user's current engine preference (if already set to MPV or Standard), and return cleanly to Settings on completion or skip.
- **Small Screens / Large Font Sizes / Long Translations:** Mobile and TV layouts must allow vertical scrolling cleanly so the option cards, MPV warning banner, unsure-use-Standard guidance, and settings-location note are never clipped or obscured behind the footer buttons.
- **Switching Back and Forth:** Toggling between Standard Player and MPV Player must immediately show/hide (or emphasize/de-emphasize) the MPV lag/playback warning without layout flicker or losing D-pad focus on TV.
- **Device Where MPV Is Unavailable:** If the user selects MPV on a device that does not support it during onboarding, the warning must remain visible and the wizard must still complete cleanly without crashing (existing runtime fallback behavior in the player continues to apply when playing media).
- **Skipping on Step 1 ("Skip & Use Defaults"):** Users who skip the entire wizard must end up with **Standard Player** configured as their default engine.

## Out of Scope
- Modifying the internal playback behavior, decoding pipeline, or runtime fallback logic of the Standard or MPV video engines.
- Adding an **Auto** engine option card or advanced MPV settings (e.g., custom `mpv.conf`, hardware decoding toggles) inside the onboarding wizard.
- Changing the layout or behavior of **Settings → Media & Player Settings**.
- Re-prompting existing users who have already completed onboarding to revisit the wizard automatically.

## Success Criteria
- [ ] Both Mobile and Android TV Quick Setup wizards include the new **UFM Media Player** step with accurate step counters (e.g., X of 13 on Mobile, X of 10 on TV).
- [ ] **Standard Player** is selected by default on first-time setup and applied when skipping the wizard from an earlier step.
- [ ] Clear guidance informs users that if they are unsure, they should use **Standard Player**.
- [ ] Selecting **MPV Player** clearly displays a warning stating that if unsupported, videos will lag and have playback issues.
- [ ] The screen clearly explains that the setting can be changed later in **Settings → Media & Player Settings**.
- [ ] Back, Next, Skip Remaining, and Start Browsing navigation work seamlessly in both first-run onboarding and reconfigure mode across Mobile and Android TV.
- [ ] The selected engine persists and matches the active selection shown in **Settings → Media & Player Settings**.
- [ ] On Android TV, all focused, selected/checked, and unfocused states comply with the focus and readability standard (respecting the active Colorblind Palette), and all text remains legible on both mobile and TV screens including with larger font sizes.
- [ ] All user-facing strings use localized string resources with translations verified.
