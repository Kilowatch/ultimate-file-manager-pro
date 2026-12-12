# Specification: Variable Hold-to-Speed Scrubbing in UFM Media Player

## Overview
Enhance the existing long-press fast-forward gesture in the UFM Media Player so that holding on the video starts playback at 2.0x speed as before, while allowing the user to slide their finger horizontally without lifting it to dynamically step through higher playback speeds from 2.0x up to 4.0x in 0.25x increments. Releasing the finger immediately restores normal playback speed (or the user's pre-hold playback speed), accompanied by a polished floating frosted-glass speed pill, a horizontal stepped speed ruler/bar, and subtle haptic feedback on each step.

## Platform & Flavour Scope
- **Platforms:** Mobile (touchscreen) — full-screen UFM Media Player and Twin Window player pane. Android TV is unaffected (no touch drag).
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes (if applicable):** N/A (Media Player feature).

## User Stories
- As a mobile viewer, I want to long-press on a video to start 2.0x fast-forward and slide my finger right to ramp up to 2.25x, 2.5x, ..., 4.0x so I can skim long scenes at my preferred pace without opening menus.
- As a mobile viewer, I want to slide my finger back left while still holding to step the speed back down toward 2.0x if I overshot my target speed.
- As a mobile viewer, I want clear, professional visual feedback (a floating frosted-glass speed pill with a stepped speed ruler) and subtle haptic ticks as I cross each speed tier so I always know the exact speed selected.
- As a mobile viewer, I want playback to smoothly return to normal speed the instant I lift my finger so I never get stuck at high speed.

## Functional Requirements
- **FR-01 — Hold-to-Start at 2.0x:** Long-pressing on the video playback surface (when hold-to-speed is enabled and video is not locked/zoomed) immediately activates variable hold-speed mode starting at `2.0x` playback speed.
- **FR-02 — Horizontal Scrubbing Across 0.25x Steps:** While continuing to hold after the long-press triggers, dragging horizontally to the right steps the active playback speed upward through discrete `0.25x` increments: `2.0x`, `2.25x`, `2.5x`, `2.75x`, `3.0x`, `3.25x`, `3.5x`, `3.75x`, `4.0x`.
- **FR-03 — Bidirectional Clamped Adjustment:** Dragging horizontally back to the left while still holding steps the playback speed back down through the same `0.25x` increments, clamped to the `[2.0x, 4.0x]` range (never dropping below `2.0x` or exceeding `4.0x` during the hold gesture).
- **FR-04 — Real-Time Playback Speed Application:** Each time the finger crosses into a new speed step, the player's playback speed updates immediately to that step's multiplier.
- **FR-05 — Clean Release to Normal Speed:** Lifting the finger (or gesture cancellation) immediately ends hold-speed mode, dismisses the speed overlay, and restores the playback speed to normal (`1.0x`, or the speed that was active prior to the long press).
- **FR-06 — Professional Frosted-Glass HUD & Stepped Ruler:** While hold-speed mode is active, display a floating frosted-glass overlay near the top-center of the player containing:
  - The active speed multiplier badge (formatted cleanly, e.g. `2x`, `2.25x`, `2.5x`, `4x` with fast-forward indicator)
  - A horizontal stepped speed ruler/bar showing the `2.0x`–`4.0x` range with tick marks for the steps, a highlighted active step/track fill, and a subtle directional hint while at `2.0x` (e.g., swipe right to increase speed).
- **FR-07 — Haptic Feedback:** Trigger a crisp, subtle haptic tick each time the selected speed step changes (as well as when hold-speed initially activates).
- **FR-08 — Gesture Isolation:** Once hold-speed mode is active, horizontal and vertical finger movements must not trigger seek, brightness, or volume gestures until the finger is released.
- **FR-09 — Twin Window Support:** The same long-press + horizontal speed-scrubbing gesture and scaled HUD must work in both the full-screen UFM Media Player and the Twin Window player pane.

## Non-Functional Requirements
- **NFR-01 — Responsiveness & Smoothness:** Speed changes and HUD updates must track finger movement with zero perceptible lag and smooth visual transitions (fade-in/out and smooth indicator/highlight movement).
- **NFR-02 — Ergonomic Drag Distance:** The horizontal drag distance required per `0.25x` step must feel natural on both phone and tablet screens (usable comfortably with one thumb without running off the screen edge before reaching `4.0x`).
- **NFR-03 — Theme & Accessibility:** The frosted-glass pill and stepped ruler must remain legible over both bright and dark video frames, and respect any active high-contrast / colorblind accent styling where applicable.
- **NFR-04 — Localization:** Any user-visible hint or label text must use translatable string resources (no hardcoded English strings).

## Edge Cases & Error States
- **Touch near right edge of screen:** If the user starts the long press near the right edge of the screen, the remaining horizontal space may be small; the gesture should still allow reaching higher speeds or clamp gracefully without crashing or jumping erratically.
- **Paused video:** Long-pressing while playback is paused should behave consistently with existing hold-to-speed rules (either ignored when paused or not leaving the player in an inconsistent speed state).
- **Gesture interruption / system dialog / incoming call:** If the touch stream is cancelled (`ACTION_CANCEL`) or the player loses focus/pauses mid-hold, hold-speed mode must immediately terminate, hide the overlay, and restore the pre-hold playback speed.
- **Locked controls / Zoomed video:** When player screen lock is active or video is zoomed/panned, long-press hold-speed must remain disabled so it does not conflict with lock/pan behavior.
- **Audio-only or unsupported playback speed media:** If the underlying media cannot change speed or is audio-only without gesture surface, fail gracefully without leaving stuck UI overlays.
- **Pre-hold custom speed:** If the user already had a custom speed set (e.g. `1.25x` or `1.5x`) before long-pressing, releasing the finger restores that prior speed (or `1.0x` if normal) cleanly.

## Out of Scope
- Android TV D-pad or remote-control speed scrubbing.
- Speeds below `2.0x` or above `4.0x` during the hold-to-speed gesture.
- Locking/pinning the hold-speed mode so it stays active after releasing the finger.
- Changing the existing double-tap seek or dedicated speed-picker menu behavior.

## Success Criteria
- [ ] Long-pressing the video starts `2.0x` playback and displays the floating frosted-glass speed pill + stepped speed ruler.
- [ ] Sliding right while holding smoothly steps through `2.0x`, `2.25x`, `2.5x`, `2.75x`, `3.0x`, `3.25x`, `3.5x`, `3.75x`, and `4.0x` with real-time playback speed updates and haptic ticks.
- [ ] Sliding back left while holding steps speed back down cleanly, clamped at `2.0x`.
- [ ] Releasing the finger (or cancelling the touch) immediately hides the HUD and restores the pre-hold playback speed.
- [ ] Works consistently in both the full-screen UFM Media Player and Twin Window player pane without triggering seek/brightness/volume gestures mid-hold.
- [ ] Visual presentation looks polished and remains clearly readable over both bright and dark video content.
