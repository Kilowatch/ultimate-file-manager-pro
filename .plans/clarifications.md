# Clarifications: MPV Engine Reliability (False "Unavailable", Hidden Engine Option, Audio-Only Playback)

## Status
Answers received — ready for /tasks

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** How should the AUTO Video Renderer behave to prevent audio-only / black-video clips?
**A:** Default `AUTO` to `gpu` + OpenGL ES everywhere (users can still manually pick `gpu-next (Vulkan)` or `gpu-next (OpenGL)` in Settings or Quick Menu).

### UI and Layout
**Q2.** How should the "Re-test MPV Pro Engine" recovery action appear in Media & Player Settings?
**A:** Show only when MPV is flagged unsupported or in session fallback (keeps Settings clean otherwise).

**Q3.** Should the in-player Quick Menu and Onboarding screen also show MPV greyed/disabled instead of hiding/allowing selection when unsupported?
**A:** Update all three (Media & Player Settings, Quick Menu, and Onboarding) so MPV is always shown greyed/disabled when unsupported.

### Error Handling and Loading States
**Q4.** When the no-video watchdog auto-recovers a clip that has audio but no video, how should it notify the user?
**A:** Recover silently for `mediacodec-copy` / OpenGL steps; only show a status pill/Toast if falling back to Software (`hwdec=no`) or Standard Engine.

## Spec / Plan Impact
All four confirmed answers match the existing `.plans/spec.md` and `.plans/plan.md` design. No changes to `spec.md` or `plan.md` are required.

## Confirmed — Ready for /tasks
All ambiguities are resolved and recorded. Proceed to `/tasks`.
