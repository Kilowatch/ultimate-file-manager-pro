# Clarifications: Fix Android TV Playback Speed Picker Crash

## Status
No ambiguities found — ready for `/tasks`.

## Questions and Answers
None required. All requirements in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and architectural details in [plan.md](file:///F:/Share/UFM/.plans/plan.md) are fully specified by the crash report (`error.txt`) and existing `BasePlayerPanelDialog` / `UFMPlayerActivity` conventions:
- **UI & TV Focus Standard:** `TvPlaybackSpeedDialog` extends `BasePlayerPanelDialog`, inheriting `dialog_player_panel_tv.xml`, `selector_tv_button`, `tv_button_text_selector`, and automatic initial D-pad focus.
- **State Restoration:** `TvPlaybackSpeedDialog` is a public top-level class with a public no-arg constructor, and `BasePlayerPanelDialog.onCreateView` handles `savedInstanceState != null` by dismissing cleanly (`dismissAllowingStateLoss()`).
- **Strings & Flavours:** Reuses existing `R.string.player_action_speed` and `R.string.player_speed_toast`; applies uniformly to all flavours (`google`, `amazon`, `foss`).
- **Scope:** Confirmed `UFMPlayerActivity.kt:2699` is the only anonymous `Fragment` / `DialogFragment` subclass in `app/src/main/java`.

## Spec / Plan Impact
None — `spec.md` and `plan.md` are aligned with no outstanding changes.

## Confirmed — Ready for /tasks
Ready to proceed to `/tasks`.
