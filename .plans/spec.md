# Specification: Android TV Media Player Control Focus Labels

## Overview
On Android TV, the UFM Media Player relies heavily on icon-only controls across its bottom transport bar, customizable action strip, left side dock, top header, and overlay drawer headers. This feature introduces the same non-jumping, frosted-glass floating focus hint pill used on the browsing toolbar icons so users immediately see what each focused control does (e.g., *Play*, *Pause*, *Next*, *Skip Back 10s*, *Subtitles*) as they navigate with a D-pad remote.

## Platform & Flavour Scope
- **Platforms:** Android TV only (Mobile touch player is unchanged)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to the standalone UFM Media Player on Android TV)

## User Stories
- As an Android TV user, I want to see a concise text label whenever I move D-pad focus onto a media player icon button so that I know exactly what the button will do before pressing OK.
- As an Android TV user, I want playback labels to reflect the current state (such as *Play* vs. *Pause* and the configured skip interval) so that the hint is always accurate.
- As an Android TV user, I want the label to stay fully visible inside the screen bounds without shifting or jumping the control layout as I navigate quickly between buttons.

## Functional Requirements
- FR-01: Display a frosted-glass floating label pill matching the browsing toolbar focus hint style whenever an icon-only control in the Android TV UFM Media Player receives D-pad focus.
- FR-02: Attach focus label hints to **all** TV player icon-only controls:
  - Bottom transport bar controls (Previous, Skip Back, Play/Pause, Skip Forward, Next, Playlist)
  - Dynamically populated customizable controls strip buttons
  - Left side dock controls (Quick Menu, Subtitles, Lyrics, Audio Track, Repeat, Shuffle, Settings, Aspect Mode, and SVG animation controls when visible)
  - Top bar Back button
  - Playlist drawer Close button and Track sheet Subtitle Style button (when visible)
- FR-03: Use smart positioning relative to the focused control so the pill never clips off-screen or covers the focused button:
  - **Bottom transport bar & customizable controls strip:** centered above the focused button
  - **Left side dock:** vertically centered to the right of the focused button
  - **Top bar Back, Playlist drawer Close, and Track sheet Subtitle Style:** centered below the focused button
- FR-04: Clamp horizontal and vertical pill placement safely within the visible screen boundaries with comfortable edge margin.
- FR-05: Support dynamic labels where state or user settings change the action:
  - Play/Pause displays *Play* when paused/stopped and *Pause* when actively playing, updating immediately if toggled while focused.
  - Skip Back and Skip Forward reflect the user's configured seek interval (e.g., *Skip back 10s*, *Skip forward 10s*).
  - Repeat and Shuffle display static short action names (*Repeat*, *Shuffle*).
  - Other toggleable controls (e.g., Aspect Mode, Subtitles) reflect concise human-readable action names.
- FR-06: Update the pill text immediately without flickering or leaving stale labels when D-pad focus moves directly from one attached control to another.
- FR-07: Dismiss the pill cleanly whenever:
  - D-pad focus moves to a non-hinted control (such as the seek bar or a playlist item).
  - The player controls auto-hide during playback.
  - An overlay drawer or track sheet opens/closes and changes focus away from the anchor button.
  - The media player screen is paused, stopped, or destroyed.
- FR-08: Do not alter existing D-pad focus traversal, click/OK actions, or playback auto-hide timing.
- FR-09: All displayed label strings must use localized string resources (no hardcoded English text), including updating any modified strings consistently across translations.
- FR-10: Add a TV-only toggle option in **Media & Player Settings** allowing users to enable or disable the player control floating focus hint pills:
  - Enabled by default.
  - Persisted across app restarts.
  - When disabled, no floating focus hint pills are displayed in the Android TV UFM Media Player; when re-enabled, they appear immediately on subsequent focus changes.
  - Not shown on Mobile (phone/tablet) Media & Player Settings.
- FR-11: **Android TV Focus & Button Readability Compliance:**
  - **Focused State:** Attached TV player buttons and the new Media & Player Settings toggle row continue to display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text/icons.
  - **Selected / Checked State (Unfocused):** Toggleable TV player controls (e.g., Repeat, Shuffle, Subtitles active) and the settings toggle continue to visibly indicate their active state even when unfocused.
  - **Unfocused State:** Unfocused TV player buttons and the settings toggle remain clearly readable with their frosted-glass surface/outline and crisp bright white text/icons. The floating label pill itself uses high-contrast bright primary text on the frosted-glass pill background so it remains legible over both bright and dark video frames.

## Non-Functional Requirements
- NFR-01: Zero layout shift — showing, updating, or hiding the floating pill must never reflow or jump the video surface, transport bar, or side dock.
- NFR-02: Low overhead — displaying and repositioning the pill must be instantaneous during rapid D-pad key presses with no frame drops during video playback.
- NFR-03: Accessibility — labels reuse concise, meaningful descriptions compatible with screen readers / TalkBack.
- NFR-04: Visual consistency — typography, padding, corner radius, border, elevation, and frosted-glass appearance match the existing Android TV browsing toolbar focus hint pill.

## Edge Cases & Error States
- Controls auto-hiding while a button still has D-pad focus must dismiss the pill immediately so no orphan label floats over unobstructed video.
- Rapid left/right/up/down D-pad navigation across adjacent buttons must never show two pills at once or leave the previous button's pill stuck on screen.
- Buttons whose visibility changes dynamically (e.g., Lyrics shown only for audio with lyrics, SVG animation buttons shown only for animated SVGs, customizable strip buttons added/reordered) must still show the correct label when visible and never show a label when hidden or detached.
- Very long translated labels must be constrained to a single line with clean ellipsis and clamped inside the screen margins.
- Pressing Play/Pause, Repeat, or Shuffle via OK/Enter or media remote key while the button stays focused should refresh the visible pill label if the action state changes.
- Leaving or finishing the player activity while a pill is visible must dismiss it safely without crashing or leaking window references.
- Side dock pill positioned to the right must not overlap or obstruct focus interaction with the track selection sheet when that sheet is open.
- If the user opens Media & Player Settings from the player, toggles the floating focus hint pill option off (or back on), and returns to the player, the change must take effect immediately without restarting the app or video.

## Out of Scope
- Mobile / phone / tablet touch player control labels or tooltips.
- Changing the player layout customizer UI or adding new player actions.
- Adding focus hint pills to non-icon controls that already display text (such as playlist items, track sheet rows, or chapter seek pill).
- Changing the existing browsing toolbar focus hint pill appearance or behavior.

## Success Criteria
- [ ] Every icon-only button across the TV player's bottom transport bar, customizable controls strip, left side dock, top bar Back button, playlist drawer Close button, and track sheet Subtitle Style button displays the frosted-glass focus hint pill when focused with a D-pad remote.
- [ ] Pills appear above bottom controls, to the right of left side dock controls, and below top/header controls, always clamped cleanly inside the screen edges.
- [ ] Play/Pause updates dynamically between *Play* and *Pause*, and Skip Back / Skip Forward reflect the configured seek interval.
- [ ] Navigating quickly across controls transitions the pill smoothly with no flicker, duplicate pills, or layout jumping.
- [ ] Auto-hiding controls, moving focus to the seek bar or playlist, opening/closing overlays, or exiting the player dismisses the pill immediately with no orphaned overlays or crashes.
- [ ] A TV-only toggle in **Media & Player Settings** lets users enable or disable the floating focus hint pills, defaults to **enabled**, persists across restarts, and takes effect immediately when returning to the player.
- [ ] All focused, selected/checked, and unfocused button states comply with the Android TV focus & readability standard (respecting the active Colorblind Palette), and the pill remains readable over both light and dark video frames.
- [ ] All label text is sourced from localized string resources.
