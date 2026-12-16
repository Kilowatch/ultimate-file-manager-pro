# Clarifications: Reliable Local & Network Video Playback, One-Time MPV Capability Lock & Cascade-Skip Prevention

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** When the one-time MPV capability probe succeeds during the very first video, what should happen to that currently playing video?
**A:** Switch the 1st video to MPV Pro immediately after the probe succeeds (closes Standard stream first and opens MPV Pro at the current position, preserving playing state — zero concurrent streams, never skipping or pausing).

**Q3.** How should devices that already had the old `mpv_auto_disabled_on_device = true` flag set before this update be handled?
**A:** Run the new one-time native capability check once after updating (so devices hit by the old transient proxy/connection bug aren't falsely locked out of MPV).

### UI and Layout
**Q2.** On a device permanently locked to Standard Engine (MPV unsupported), how should Media Player Settings display the Video Playback Engine option?
**A:** Hide both **Video Playback Engine** and **Video Decoder Mode** rows completely (cleanest for Mobile & TV D-pad).

**Q4.** For the Twin Window Video Player, how should engine selection be exposed?
**A:** Respect the global engine preference automatically with single-track fallback and error dialog (no extra engine-switcher toolbar button in Twin Window).

## Spec / Plan Impact
- **`.plans/spec.md`**: No changes required — all 4 answers are fully consistent with FR-01, FR-02, FR-03, FR-03a, FR-11, and FR-12.
- **`.plans/plan.md`**: Updated the `MPV_SUPPORT_UNKNOWN` probe-success flow in `UFMPlayerActivity` and `TwinWindowPlayerFragment` to reflect **Q1** (sequential close-Standard → resume-MPV-at-currentPos handover immediately after the one-time probe succeeds, with zero concurrent streams and no pause/skip). **Q2**, **Q3**, and **Q4** already matched `plan.md`.

## Confirmed — Ready for /tasks
All questions are answered and `.plans/plan.md` is synchronized. Ready to proceed to `/tasks`.
